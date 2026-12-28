package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayActorEntity;
import dev.minecome.gameplay.GameplayThrows;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import dev.minecome.gameplay.GameplayProjectiles;
import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.projectile.thrown.ThrownEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Predicate;

/** Yarn 1.21.1+build.3 EnderPearlEntity.tick calls the inherited tick at
 * 43. ThrownEntity.tick 11 queries the segment and 27 handles contact.
 * Keep the subsequent movement, drag and gravity (36..188) vanilla. */
@Mixin(ThrownEntity.class)
abstract class GameplayThrownMixin {
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void minecome$await(CallbackInfo callback){
        if((Object)this instanceof ThrownItemEntity item&&GameplayThrows.profile(item)!=null&&
                GameplayProjectiles.beforeTick(item,false))
            callback.cancel();
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/projectile/ProjectileUtil;getCollision(Lnet/minecraft/entity/Entity;Ljava/util/function/Predicate;)Lnet/minecraft/util/hit/HitResult;"))
    private HitResult minecome$contact(Entity entity,Predicate<Entity> filter,Operation<HitResult> original){
        if(!(entity instanceof ThrownItemEntity item)||GameplayThrows.profile(item)==null||entity.getWorld().isClient||
                !(item.getOwner() instanceof ServerPlayerEntity)||!GameplaySession.controlsPlayerTravel())
            return original.call(entity,filter);
        var movement=GameplaySession.commandMovement();
        if(movement==null||!movement.ready())return original.call(entity,filter);
        // Native actors are already covered by the swept host ray. An
        // approximate Minecraft proxy must never win an earlier contact.
        var vanilla=original.call(entity,filter.and(e->!(e instanceof GameplayActorEntity)));
        return GameplayProjectiles.thrownHit(item,vanilla,movement.surface());
    }
    @Inject(method="tick",at=@At("RETURN"))
    private void minecome$next(CallbackInfo callback){
        if(!((Object)this instanceof ThrownItemEntity item)||GameplayThrows.profile(item)==null)return;
        if(!item.isRemoved()&&item.getOwner() instanceof ServerPlayerEntity owner&&GameplaySession.controlsPlayerTravel()){
            var movement=GameplaySession.commandMovement();
            if(movement==null||!movement.keepThrow(owner,item.getPos(),item instanceof EnderPearlEntity))item.discard();
        }
        GameplayProjectiles.afterTick(item,false);
    }
}
