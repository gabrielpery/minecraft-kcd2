package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.minecome.terrain.GameplayScenery;
import java.util.List;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Inspected Minecraft 1.21.1 Yarn build 3 Entity.adjustMovementForCollisions(Vec3d).
 * World.getEntityCollisions at bytecode 15 supplies both the normal resolution
 * and the step-up retry. Let vanilla resolve all walls and blocks in one sweep. */
@Mixin(Entity.class)
abstract class GameplaySceneryMixin {
    @ModifyExpressionValue(method="adjustMovementForCollisions(Lnet/minecraft/util/math/Vec3d;)Lnet/minecraft/util/math/Vec3d;",
            at=@At(value="INVOKE",target="Lnet/minecraft/world/World;getEntityCollisions(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/Box;)Ljava/util/List;"))
    private List<VoxelShape> minecome$scenery(List<VoxelShape> collisions,Vec3d motion){
        return GameplayScenery.collisions((Entity)(Object)this,motion,collisions);
    }
}
