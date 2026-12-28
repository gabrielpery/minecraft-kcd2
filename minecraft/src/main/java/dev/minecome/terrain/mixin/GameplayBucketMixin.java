package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BucketItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 BucketItem.use, instructions 28 (raycast), 161
 * (tryDrainFluid), 303 (placeFluid), 218/360 (exchangeStack). Supply the
 * same aimed hit on both sides. All changes are still made by vanilla. */
@Mixin(BucketItem.class)
public abstract class GameplayBucketMixin {
    @WrapOperation(method="use",at=@At(value="INVOKE",target=
            "Lnet/minecraft/item/BucketItem;raycast(Lnet/minecraft/world/World;Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/world/RaycastContext$FluidHandling;)Lnet/minecraft/util/hit/BlockHitResult;"))
    private BlockHitResult minecome$bucketAim(World world,PlayerEntity player,RaycastContext.FluidHandling handling,
                                               Operation<BlockHitResult> vanilla){
        var controller=GameplaySession.worldController();
        var hit=controller==null?null:controller.bucketAim(world,player,handling);
        return hit!=null?hit:vanilla.call(world,player,handling);
    }

    @Inject(method="use",at=@At("RETURN"))
    private void minecome$bucketResult(World world,PlayerEntity player,Hand hand,CallbackInfoReturnable<TypedActionResult<ItemStack>> result){
        var controller=GameplaySession.worldController();
        if(controller!=null&&!world.isClient&&hand==Hand.MAIN_HAND)
            controller.bucketResult(world,player,result.getReturnValue().getResult().isAccepted());
    }
}
