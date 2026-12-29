package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GroundCollision;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Yarn 1.21.1+build.3 FishingBobberEntity.tick 601..608 calls
 * move(SELF, getVelocity()) after gravity. Keep an owned line over
 * sampled terrain while leaving water, collisions and catches to vanilla. */
@Mixin(FishingBobberEntity.class)
public abstract class GroundFishingMixin {
    @ModifyArg(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/entity/projectile/FishingBobberEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"),index=1)
    private Vec3d minecome$castingEdge(Vec3d velocity){
        var hook=(FishingBobberEntity)(Object)this;
        var owner=hook.getPlayerOwner();
        return owner!=null&&owner.fishHook==hook?GroundCollision.supportedMotion(hook,velocity):velocity;
    }
}
