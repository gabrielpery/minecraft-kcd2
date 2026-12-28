package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GroundCollision;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ExperienceOrbEntity.class)
public abstract class GroundOrbCollisionMixin {
    // Inspected Yarn 1.21.1+build.3 ExperienceOrbEntity.tick 335..338.
    @ModifyArg(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/entity/ExperienceOrbEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"),index=1)
    private Vec3d minecome$terrainEdge(Vec3d velocity){
        var entity=(ExperienceOrbEntity)(Object)this;
        return GroundCollision.supportedMotion(entity,velocity);
    }
}
