package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GroundCollision;
import net.minecraft.entity.ItemEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pinned ItemEntity.tick noClip/pushOutOfBlocks path inspected in
 * runtime/evidence/dropped-item-source-20261108/ItemEntity.txt. */
@Mixin(ItemEntity.class)
public abstract class GroundItemCollisionMixin {
    @Inject(method="tick",at=@At("HEAD"))
    private void minecome$recoverFractionalTerrain(CallbackInfo callback){
        GroundCollision.recoverItem((ItemEntity)(Object)this);
    }
    // Inspected Yarn 1.21.1+build.3 ItemEntity.tick 261..264.
    @ModifyArg(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/entity/ItemEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"),index=1)
    private Vec3d minecome$terrainEdge(Vec3d velocity){
        var entity=(ItemEntity)(Object)this;
        return GroundCollision.supportedMotion(entity,velocity);
    }
}
