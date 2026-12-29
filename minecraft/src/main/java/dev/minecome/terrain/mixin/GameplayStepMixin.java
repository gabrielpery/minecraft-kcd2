package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GameplayGlideSafety;
import dev.minecome.terrain.GroundCollision;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Inspected Minecraft 1.21.1 Yarn build 3 Entity.move(MovementType, Vec3d).
 * Both noClip and normal movement take the displacement argument before
 * collision resolution. Keep both the ridden horse and free horses
 * on the installed surface. Riding movement is predicted on the client
 * while a loose horse moves on the integrated server. */
@Mixin(Entity.class)
public abstract class GameplayStepMixin {
    @ModifyVariable(method="move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V",
        at=@At("HEAD"),argsOnly=true,ordinal=0)
    private Vec3d minecome$limitStep(Vec3d step){
        if((Object)this instanceof HorseEntity horse)return GroundCollision.supportedMotion(horse,step);
        return (Object)this instanceof ClientPlayerEntity player?GameplayGlideSafety.limitStep(player,step):step;
    }
}
