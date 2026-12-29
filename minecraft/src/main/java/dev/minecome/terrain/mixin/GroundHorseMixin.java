package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 LivingEntity.onDismounted 76..93 calls
 * AbstractHorseEntity.updatePassengerForDismount. Its default block
 * search cannot see a captured floor under a rider. */
@Mixin(AbstractHorseEntity.class)
public abstract class GroundHorseMixin {
    @Inject(method="updatePassengerForDismount",at=@At("HEAD"),cancellable=true)
    private void minecome$landing(LivingEntity rider,CallbackInfoReturnable<Vec3d> result){
        if((Object)this instanceof HorseEntity horse&&rider instanceof ServerPlayerEntity player){
            var target=GameplaySession.passengerLanding(horse,player);
            if(target!=null)result.setReturnValue(target);
        }
    }
}
