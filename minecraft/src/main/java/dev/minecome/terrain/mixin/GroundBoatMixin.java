package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import dev.minecome.terrain.GroundCollision;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BoatEntity.class)
public abstract class GroundBoatMixin {
    // Pinned Yarn 1.21.1+build.3 BoatEntity.tick 161..196 applies paddles
    // before moving. Keep the complete hull on the sampled side of an edge.
    @ModifyArg(method="tick",at=@At(value="INVOKE",target=
            "Lnet/minecraft/entity/vehicle/BoatEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"),index=1)
    private Vec3d minecome$limitHull(Vec3d movement){
        return GroundCollision.supportedMotion((BoatEntity)(Object)this,movement);
    }

    // LivingEntity.onDismounted 76 calls BoatEntity.updatePassengerForDismount.
    // Its ordinary block search cannot see the captured floor.
    @Inject(method="updatePassengerForDismount",at=@At("HEAD"),cancellable=true)
    private void minecome$landing(LivingEntity rider,CallbackInfoReturnable<Vec3d> result){
        if(rider instanceof ServerPlayerEntity player){
            var point=GameplaySession.passengerLanding((BoatEntity)(Object)this,player);
            if(point!=null)result.setReturnValue(point);
        }
    }
}
