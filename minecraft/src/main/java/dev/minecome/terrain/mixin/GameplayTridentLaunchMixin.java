package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.TridentEntity;
import net.minecraft.item.TridentItem;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 TridentItem.onStoppedUsing
 * 145 sets velocity. 167 inserts only a thrown trident, after the pickup policy. */
@Mixin(TridentItem.class)
public abstract class GameplayTridentLaunchMixin {
    @WrapOperation(method="onStoppedUsing",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/World;spawnEntity(Lnet/minecraft/entity/Entity;)Z"))
    private boolean minecome$launch(World world,Entity shot,Operation<Boolean> original){
        boolean spawned=original.call(world,shot);
        if(spawned&&shot instanceof TridentEntity projectile)GameplayProjectiles.launched(projectile);
        return spawned;
    }
}
