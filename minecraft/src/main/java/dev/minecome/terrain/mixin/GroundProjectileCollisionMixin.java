package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.minecome.gameplay.GameplayActorEntity;
import net.minecraft.entity.projectile.ArrowEntity;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

/** Exact 1.21.1 tick/ray hooks inspected in projectile-impact-source-20261109. */
@Mixin(PersistentProjectileEntity.class)
public abstract class GroundProjectileCollisionMixin implements GameplayProjectiles.GroundState {
    @Shadow protected boolean inGround;
    @Override public boolean minecome$embedded(){return inGround;}
    // Yarn 1.21.1+build.3 PersistentProjectileEntity.onEntityHit calls
    // Entity.damage at 301, then onHit at 400 on success. See the inspected
    // bytecode in runtime/evidence/harming-20261230-1353.
    @WrapMethod(method="onEntityHit")
    private void minecome$arrowEffects(EntityHitResult hit,Operation<Void> original){
        if(hit.getEntity() instanceof GameplayActorEntity actor&&(Object)this instanceof ArrowEntity arrow)
            actor.duringArrow(arrow,()->original.call(hit));
        else original.call(hit);
    }
    // Yarn 1.21.1+build.3, PersistentProjectileEntity bytecode 0..16 in
    // flight-reply-20261230-1540: setPosition followed by setRotation.
    // A packet can run after clientTick and before the next render.
    @Inject(method="updateTrackedPositionAndAngles(DDDFFI)V",at=@At("RETURN"))
    private void minecome$keepSettledRotation(CallbackInfo callback){
        GameplayProjectiles.afterTrackedUpdate((PersistentProjectileEntity)(Object)this);
    }
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void minecome$awaitNativeSegment(CallbackInfo callback){if(GameplayProjectiles.beforeTick((PersistentProjectileEntity)(Object)this,inGround))callback.cancel();}
    @Inject(method="tick",at=@At("RETURN"))
    private void minecome$publishNativeSegment(CallbackInfo callback){GameplayProjectiles.afterTick((PersistentProjectileEntity)(Object)this,inGround);}
    @Redirect(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/world/World;raycast(Lnet/minecraft/world/RaycastContext;)Lnet/minecraft/util/hit/BlockHitResult;"))
    private BlockHitResult minecome$nativeScenery(World world,RaycastContext context){return GameplayProjectiles.blockHit((PersistentProjectileEntity)(Object)this,world,context);}
    @Inject(method="onBlockHit",at=@At("HEAD"))
    private void minecome$confirmNativeScenery(BlockHitResult hit,CallbackInfo callback){GameplayProjectiles.onBlockHit((PersistentProjectileEntity)(Object)this,hit);}
    @Inject(method="canHit",at=@At("RETURN"),cancellable=true)
    private void minecome$exactNativeActor(Entity candidate,CallbackInfoReturnable<Boolean> callback){if(callback.getReturnValueZ()&&!GameplayProjectiles.allowEntity((PersistentProjectileEntity)(Object)this,candidate))callback.setReturnValue(false);}
    @Inject(method="getEntityCollision",at=@At("RETURN"),cancellable=true)
    private void minecome$nativeActorContact(Vec3d from,Vec3d to,CallbackInfoReturnable<EntityHitResult> callback){callback.setReturnValue(GameplayProjectiles.entityHit((PersistentProjectileEntity)(Object)this,from,to,callback.getReturnValue()));}
}
