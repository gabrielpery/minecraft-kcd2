package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GameplayGlideSafety;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Inspected Minecraft 1.21.1 Yarn build 3 Entity.move(MovementType, Vec3d).
 * Both noClip and normal movement take the displacement argument before
 * collision resolution. Limit only the attached local player's displacement. */
@Mixin(Entity.class)
public abstract class GameplayStepMixin {
    @ModifyVariable(method="move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V",
        at=@At("HEAD"),argsOnly=true,ordinal=0)
    private Vec3d minecome$limitStep(Vec3d step){
        return (Object)this instanceof ClientPlayerEntity player?GameplayGlideSafety.limitStep(player,step):step;
    }
}
