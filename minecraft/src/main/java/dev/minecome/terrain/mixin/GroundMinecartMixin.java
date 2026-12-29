package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayCartActions;
import dev.minecome.terrain.GroundCollision;
import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.vehicle.MinecartEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(AbstractMinecartEntity.class)
public abstract class GroundMinecartMixin {
    // Yarn 1.21.1+build.3 LivingEntity.onDismounted 76..93 uses this
    // destination. AbstractMinecartEntity.updatePassengerForDismount
    // normally scans block states, which miss captured terrain in AIR.
    @Inject(method="updatePassengerForDismount",at=@At("HEAD"),cancellable=true)
    private void minecome$landing(LivingEntity rider,CallbackInfoReturnable<Vec3d> result){
        if((Object)this instanceof MinecartEntity cart&&rider instanceof ServerPlayerEntity player){
            var target=GameplaySession.passengerLanding(cart,player);
            if(target!=null)result.setReturnValue(target);
        }
    }
    // Yarn 1.21.1+build.3 AbstractMinecartEntity.moveOnRail 827
    // and moveOffRail 67 both use vanilla move(SELF,velocity).
    @ModifyArg(method={"moveOnRail","moveOffRail"},at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/vehicle/AbstractMinecartEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"),index=1,require=2)
    private Vec3d minecome$terrainEdge(Vec3d move){
        var cart=(AbstractMinecartEntity)(Object)this;
        return GameplayCartActions.supported(cart)?GroundCollision.supportedMotion(cart,move):move;
    }
    // Same named build, moveOnRail 752,898,972,1084. These separate
    // alignment changes bypass move(), notably on curves and slopes.
    @WrapOperation(method="moveOnRail",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/vehicle/AbstractMinecartEntity;setPosition(DDD)V"),require=4)
    private void minecome$alignment(AbstractMinecartEntity cart,double x,double y,double z,Operation<Void> call){
        if(!GameplayCartActions.supported(cart)||GroundCollision.cartSnapAllowed(cart,x,z)){
            call.call(cart,x,y,z);
        }else{
            cart.setVelocity(0,cart.getVelocity().y,0);
        }
    }
}
