package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.minecome.hud.GameplaySession;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pinned 1.21.1+build.3 EnderPearlEntity.onCollision. Only the
 * same-world server player branch is adapted. Minecraft performs the
 * teleport, particle/sound, damage and discard once, in its own order. */
@Mixin(EnderPearlEntity.class)
abstract class GameplayPearlMixin {
    // Byte 110. False follows the vanilla discard path before dismount,
    // endermite roll, teleport or player damage. Never revive a refused hit.
    @WrapOperation(method="onCollision",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/projectile/thrown/EnderPearlEntity;canTeleportEntityTo(Lnet/minecraft/entity/Entity;Lnet/minecraft/world/World;)Z"))
    private boolean minecome$admit(Entity owner,World world,Operation<Boolean> original,HitResult hit,
            @Share("landing") LocalRef<GameplayMovement.PearlLanding> accepted){
        boolean allow=original.call(owner,world);
        if(!allow||!(owner instanceof ServerPlayerEntity player)||!GameplaySession.controlsPlayerTravel())return allow;
        var controller=GameplaySession.commandMovement();
        var pearl=(EnderPearlEntity)(Object)this;
        if(controller==null||world!=player.getServerWorld()||pearl.getOwner()!=player||
                !player.networkHandler.isConnectionOpen())return false;
        var landing=controller.preparePearl(player,pearl.getPos(),hit);
        accepted.set(landing);
        return landing!=null;
    }
    // Only byte 240 supplies the position for the player's TeleportTarget.
    // Preserve velocity, rotation and post-transition behavior at 244..261.
    @ModifyExpressionValue(method="onCollision",at=@At(value="INVOKE",ordinal=0,
            target="Lnet/minecraft/entity/projectile/thrown/EnderPearlEntity;getPos()Lnet/minecraft/util/math/Vec3d;"))
    private Vec3d minecome$landing(Vec3d position,
            @Share("landing") LocalRef<GameplayMovement.PearlLanding> accepted){
        var landing=accepted.get();
        return landing==null?position:landing.target();
    }
    // Vanilla fall damage at byte 284 may have killed the owner.
    @Inject(method="onCollision",at=@At("RETURN"))
    private void minecome$complete(HitResult hit,CallbackInfo callback,
            @Share("landing") LocalRef<GameplayMovement.PearlLanding> accepted){
        var landing=accepted.get();
        if(landing!=null)GameplaySession.commandMovement().finishPearl(landing);
    }
}
