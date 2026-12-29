package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayActorEntity;
import dev.minecome.gameplay.GameplayBlasts;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.function.Predicate;

/** Yarn 1.21.1+build.3 FireworkRocketEntity.tick 249 checks wasShotAtAngle,
 * 302 moves, 317 calls ProjectileUtil, 330 processes contact and 499 expires.
 * Only a server-confirmed crossbow flight needs to delay that move to 317.
 * See runtime/evidence/latency-20261229/FireworkRocketEntity.txt. */
@Mixin(FireworkRocketEntity.class)
abstract class GameplayRocketMixin {
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void minecome$await(CallbackInfo callback){
        var rocket=(FireworkRocketEntity)(Object)this;
        if(rocket.wasShotAtAngle()&&GameplayProjectiles.beforeTick(rocket,false))callback.cancel();
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/projectile/FireworkRocketEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"))
    private void minecome$move(FireworkRocketEntity rocket,MovementType type,Vec3d movement,Operation<Void> original){
        if(!GameplayProjectiles.sweptRocket(rocket))original.call(rocket,type,movement);
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/projectile/ProjectileUtil;getCollision(Lnet/minecraft/entity/Entity;Ljava/util/function/Predicate;)Lnet/minecraft/util/hit/HitResult;"))
    private HitResult minecome$collision(Entity entity,Predicate<Entity> filter,Operation<HitResult> original){
        var rocket=(FireworkRocketEntity)(Object)this;
        if(!GameplayProjectiles.sweptRocket(rocket))return original.call(entity,filter);
        var hit=original.call(entity,filter.and(e->!(e instanceof GameplayActorEntity)));
        return GameplayProjectiles.rocketStep(rocket,hit);
    }
    @Inject(method="explodeAndRemove",at=@At("HEAD"),cancellable=true)
    private void minecome$prepare(CallbackInfo callback){
        var rocket=(FireworkRocketEntity)(Object)this;
        if(rocket.wasShotAtAngle()&&GameplayBlasts.prepareRocket(rocket))callback.cancel();
    }
    @Inject(method="tick",at=@At("RETURN"))
    private void minecome$next(CallbackInfo callback){
        var rocket=(FireworkRocketEntity)(Object)this;
        if(rocket.wasShotAtAngle())GameplayProjectiles.afterTick(rocket,false);
    }
}
