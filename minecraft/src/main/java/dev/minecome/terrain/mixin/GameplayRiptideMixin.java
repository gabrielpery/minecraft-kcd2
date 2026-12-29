package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayActorEntity;
import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Box;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Inspected Yarn 1.21.1+build.3 LivingEntity.tickRiptide byte 72 and
 * PlayerEntity.attackLivingEntity. Identify the exact vanilla contact. A
 * manual swing during the spin must not inherit its collision authority. */
@Mixin(LivingEntity.class)
abstract class GameplayRiptideMixin {
    // The same method clears the tracked flag on hit or timeout (byte 135).
    // Preserve only this actual tick for the end-of-tick camera sample.
    @Inject(method="tickRiptide",at=@At("HEAD"))
    private void minecome$observeSpin(Box before,Box after,CallbackInfo ci){
        if((Object)this instanceof ServerPlayerEntity player){
            var movement=GameplaySession.commandMovement();
            if(movement!=null)movement.observeSpin(player);
        }
    }
    @WrapOperation(method="tickRiptide",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/LivingEntity;attackLivingEntity(Lnet/minecraft/entity/LivingEntity;)V"))
    private void minecome$spinContact(LivingEntity owner,LivingEntity target,Operation<Void> original,Box before,Box after){
        if(owner instanceof ServerPlayerEntity player&&target instanceof GameplayActorEntity actor)
            actor.duringSpin(player,before,()->original.call(owner,target));
        else original.call(owner,target);
    }
}
